package io.workflowgod.server.app;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.load.LoadResult;
import io.workflowgod.core.load.Problem;
import io.workflowgod.core.load.UserFile;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.core.model.AppDefinition;
import io.workflowgod.server.WgProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Loads the app folder when the server starts. If the design changed since the last start,
 * it is saved as a new version. Cases keep the version they started on.
 *
 * <p>In the MVP a change goes live when the files change and the server restarts. The
 * propose, preview and approve screens come next and will create versions the same way.
 */
@Component
public class AppRegistry {

    private static final Logger log = LoggerFactory.getLogger(AppRegistry.class);

    /** Millisecond ticks, so times read back from the database match exactly. */
    static final Clock CLOCK = Clock.tickMillis(java.time.ZoneOffset.UTC);

    private final JdbcTemplate jdbc;
    private final Map<Integer, Engine> engines = new ConcurrentHashMap<>();
    private final Map<String, User> users;
    private final AppDefinition current;
    private final int currentVersion;

    public AppRegistry(JdbcTemplate jdbc, WgProperties props) {
        this.jdbc = jdbc;
        LoadResult r = Checker.check(props.appPath());
        if (!r.ok()) {
            String problems = r.errors().stream().map(Problem::toString).collect(Collectors.joining("\n  "));
            throw new IllegalStateException("The app in " + props.appPath().toAbsolutePath().normalize() + " has problems. Run ./wg validate on it.\n  " + problems);
        }
        this.current = r.app();
        this.currentVersion = register(r.app());
        this.users = UserFile.load(props.appPath().resolve("sample-users.yaml"));
        engines.put(currentVersion, new Engine(current, CLOCK));
        log.info("Running {} version {} ({} people in sample-users.yaml)", current.app().name(), currentVersion, users.size());
    }

    @Transactional
    int register(AppDefinition app) {
        List<Map<String, Object>> latest = jdbc.queryForList(
                "select version, content_hash from app_versions where app_key = ? order by version desc limit 1", app.app().key());
        if (!latest.isEmpty() && app.contentHash().equals(latest.get(0).get("content_hash"))) {
            return ((Number) latest.get(0).get("version")).intValue();
        }
        int next = latest.isEmpty() ? 1 : ((Number) latest.get(0).get("version")).intValue() + 1;
        jdbc.update("insert into app_versions (app_key, version, content_hash, definition) values (?, ?, ?, ?::jsonb)",
                app.app().key(), next, app.contentHash(), json(app));
        log.info("The design of {} changed, saved as version {}", app.app().name(), next);
        return next;
    }

    public AppDefinition current() {
        return current;
    }

    public int currentVersion() {
        return currentVersion;
    }

    public Engine engine() {
        return engines.get(currentVersion);
    }

    /** The engine for the version a case follows. */
    public Engine engine(int version) {
        return engines.computeIfAbsent(version, v -> {
            String def = jdbc.queryForObject("select definition::text from app_versions where app_key = ? and version = ?",
                    String.class, current.app().key(), v);
            try {
                return new Engine(Yaml.JSON.readValue(def, AppDefinition.class), CLOCK);
            } catch (Exception e) {
                throw new IllegalStateException("Could not read version " + v, e);
            }
        });
    }

    public Map<String, User> users() {
        return users;
    }

    private static String json(Object o) {
        try {
            return Yaml.JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
