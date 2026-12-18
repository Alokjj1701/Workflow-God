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
 * <p>A change goes live when the server restarts, or at once when the designer publishes it
 * ({@link #reload()}). Either way it is saved as a new version the same way.
 */
@Component
public class AppRegistry {

    private static final Logger log = LoggerFactory.getLogger(AppRegistry.class);

    /** Millisecond ticks, so times read back from the database match exactly. */
    static final Clock CLOCK = Clock.tickMillis(java.time.ZoneOffset.UTC);

    private final JdbcTemplate jdbc;
    private final Map<Integer, Engine> engines = new ConcurrentHashMap<>();
    private final WgProperties props;
    private volatile Map<String, User> users;
    private volatile AppDefinition current;
    private volatile int currentVersion;

    public AppRegistry(JdbcTemplate jdbc, WgProperties props) {
        this.jdbc = jdbc;
        this.props = props;
        reload();
    }

    /**
     * Reads the app folder again and makes it the design new cases start on. Running cases keep
     * the version they started with. Returns the version now current.
     */
    public synchronized int reload() {
        LoadResult r = Checker.check(props.appPath());
        if (!r.ok()) {
            String problems = r.errors().stream().map(Problem::toString).collect(Collectors.joining("\n  "));
            throw new IllegalStateException("The app in " + props.appPath() + " has problems. Run ./wg validate on it.\n  " + problems);
        }
        int version = register(r.app());
        engines.put(version, new Engine(r.app(), CLOCK));
        this.users = UserFile.load(props.appPath().resolve("sample-users.yaml"));
        this.current = r.app();
        this.currentVersion = version;
        log.info("Running {} version {} ({} people in sample-users.yaml)", r.app().app().name(), version, users.size());
        return version;
    }

    public java.nio.file.Path appPath() {
        return props.appPath();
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
