package io.workflowgod.server.prefs;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Named searches and filters a person saves on a list screen. Only plain values are kept (text,
 * yes/no, numbers), a few per view and a few views per screen, so a view can't grow into a store
 * for anything else. Each person sees only their own.
 */
@Service
public class SavedViews {

    /** Screens that have saved views, and whether only admins may use them. */
    public static final Map<String, Boolean> SCREENS = Map.of("home", false, "work", true);
    public static final int MAX_PER_SCREEN = 20;
    public static final int MAX_FILTERS = 12;
    public static final int MAX_NAME = 60;
    public static final int MAX_VALUE = 200;

    public record View(long id, String screen, String name, Map<String, Object> filters) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public SavedViews(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<View> list(User user, String screen) {
        checkScreen(user, screen);
        return jdbc.query("select id, screen, name, filters::text from saved_views where user_id = ? and screen = ? order by lower(name)",
                (rs, i) -> new View(rs.getLong(1), rs.getString(2), rs.getString(3), read(rs.getString(4))), user.id(), screen);
    }

    /** Saves a view by name; saving again with the same name replaces it. */
    @Transactional
    public View save(User user, String screen, String name, Map<String, Object> filters) {
        checkScreen(user, screen);
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (n.isEmpty() || n.length() > MAX_NAME) {
            throw new EngineException(EngineException.Kind.INVALID, "Give the view a name of up to " + MAX_NAME + " characters", Map.of("name", "Required"));
        }
        Map<String, Object> clean = clean(filters);
        Integer existing = jdbc.queryForObject("select count(*) from saved_views where user_id = ? and screen = ? and lower(name) <> lower(?)",
                Integer.class, user.id(), screen, n);
        boolean replacing = Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists (select 1 from saved_views where user_id = ? and screen = ? and lower(name) = lower(?))", Boolean.class, user.id(), screen, n));
        if (!replacing && existing != null && existing >= MAX_PER_SCREEN) {
            throw new EngineException(EngineException.Kind.INVALID, "You can keep " + MAX_PER_SCREEN + " saved views here; remove one first");
        }
        String body = write(clean);
        Long id = jdbc.queryForObject("""
                insert into saved_views (user_id, screen, name, filters) values (?, ?, ?, cast(? as jsonb))
                on conflict (user_id, screen, lower(name)) do update set name = excluded.name, filters = excluded.filters, updated_at = now()
                returning id""", Long.class, user.id(), screen, n, body);
        return new View(id == null ? 0 : id, screen, n, clean);
    }

    public void delete(User user, long id) {
        if (jdbc.update("delete from saved_views where id = ? and user_id = ?", id, user.id()) == 0) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no such saved view");
        }
    }

    private static void checkScreen(User user, String screen) {
        Boolean adminOnly = screen == null ? null : SCREENS.get(screen);
        if (adminOnly == null) {
            throw new EngineException(EngineException.Kind.INVALID, "Saved views work on these screens: " + String.join(", ", Set.copyOf(SCREENS.keySet())));
        }
        if (adminOnly && !user.admin()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Only admins use that screen");
        }
    }

    static Map<String, Object> clean(Map<String, Object> filters) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (filters == null) {
            return out;
        }
        if (filters.size() > MAX_FILTERS) {
            throw new EngineException(EngineException.Kind.INVALID, "A view can keep at most " + MAX_FILTERS + " filters");
        }
        for (Map.Entry<String, Object> e : filters.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (k == null || !k.matches("[A-Za-z][A-Za-z0-9_]{0,39}")) {
                throw new EngineException(EngineException.Kind.INVALID, "A filter name may use letters, numbers and _ only");
            }
            if (v == null || v instanceof Boolean || v instanceof Number) {
                out.put(k, v);
            } else if (v instanceof String s) {
                if (s.length() > MAX_VALUE) {
                    throw new EngineException(EngineException.Kind.INVALID, "Keep each filter under " + MAX_VALUE + " characters");
                }
                out.put(k, s);
            } else {
                throw new EngineException(EngineException.Kind.INVALID, "Filters may only be text, numbers or yes/no");
            }
        }
        return out;
    }

    private Map<String, Object> read(String body) {
        try {
            return json.readValue(body, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (JsonProcessingException e) {
            return Map.of();
        }
    }

    private String write(Map<String, Object> m) {
        try {
            return json.writeValueAsString(m);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
