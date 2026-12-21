package io.workflowgod.server.app;

import io.workflowgod.core.check.Checker;
import io.workflowgod.core.engine.Engine;
import io.workflowgod.core.engine.EngineException;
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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The apps this server runs: every folder under {@code apps-dir} that has an app.yaml (or just
 * {@code app-dir} when that is set). Each is loaded when the server starts; if its design changed
 * since the last start it is saved as a new version. Cases keep the version they started on.
 *
 * <p>A change goes live when the server restarts, or at once when the designer publishes it
 * ({@link #reload(String)}). Either way it is saved as a new version the same way.
 */
@Component
public class AppRegistry {

    private static final Logger log = LoggerFactory.getLogger(AppRegistry.class);

    /** Millisecond ticks, so times read back from the database match exactly. */
    public static final Clock CLOCK = Clock.tickMillis(ZoneOffset.UTC);

    /** One app: where its files are, the design new cases start on, and its sample people. */
    public record Slot(String key, Path path, AppDefinition current, int version, Map<String, User> sampleUsers) {
    }

    private final JdbcTemplate jdbc;
    private final Map<String, Engine> engines = new ConcurrentHashMap<>();
    private final Map<String, Slot> slots = new LinkedHashMap<>();

    /** Where new apps are made; null when the server runs a single app (WG_APP_DIR). */
    private final Path appsRoot;

    public AppRegistry(JdbcTemplate jdbc, WgProperties props) {
        this.jdbc = jdbc;
        this.appsRoot = props.appDir() != null && !props.appDir().isBlank() ? null
                : Path.of(props.appsDir() == null || props.appsDir().isBlank() ? "../../apps" : props.appsDir()).toAbsolutePath().normalize();
        for (Path dir : appFolders(props)) {
            Slot s = load(dir);
            slots.put(s.key(), s);
        }
        if (slots.isEmpty()) {
            throw new IllegalStateException("No apps found. Put app folders (each with an app.yaml) in " + props.appsDir());
        }
    }

    private static List<Path> appFolders(WgProperties props) {
        if (props.appDir() != null && !props.appDir().isBlank()) {
            return List.of(Path.of(props.appDir()).toAbsolutePath().normalize());
        }
        Path root = Path.of(props.appsDir() == null || props.appsDir().isBlank() ? "../../apps" : props.appsDir()).toAbsolutePath().normalize();
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(p -> Files.isRegularFile(p.resolve("app.yaml"))).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read the apps folder " + root, e);
        }
    }

    private Slot load(Path dir) {
        LoadResult r = Checker.check(dir);
        if (!r.ok()) {
            String problems = r.errors().stream().map(Problem::toString).collect(Collectors.joining("\n  "));
            throw new IllegalStateException("The app in " + dir + " has problems. Run ./wg validate on it.\n  " + problems);
        }
        int version = register(r.app());
        String key = r.app().app().key();
        engines.put(key + "#" + version, new Engine(r.app(), CLOCK));
        Map<String, User> sample = UserFile.load(dir.resolve("sample-users.yaml"));
        log.info("Running {} version {} from {}", r.app().app().name(), version, dir);
        return new Slot(key, dir, r.app(), version, sample);
    }

    public Path appsRoot() {
        return appsRoot;
    }

    /** Starts running a new app from its folder. */
    public synchronized Slot add(Path dir) {
        Slot s = load(dir);
        if (slots.containsKey(s.key())) {
            throw new EngineException(EngineException.Kind.CONFLICT, "There is already an app with the key " + s.key());
        }
        slots.put(s.key(), s);
        return s;
    }

    /** Reads an app's folder again and makes it the design new cases start on. Returns the version now current. */
    public synchronized int reload(String key) {
        Slot old = slot(key);
        Slot s = load(old.path());
        if (!s.key().equals(key)) {
            throw new IllegalStateException("The app's key changed from " + key + " to " + s.key());
        }
        slots.put(key, s);
        return s.version();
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

    public synchronized Collection<Slot> slots() {
        return new ArrayList<>(slots.values());
    }

    public synchronized boolean has(String key) {
        return slots.containsKey(key);
    }

    public synchronized Slot slot(String key) {
        Slot s = slots.get(key);
        if (s == null) {
            throw new EngineException(EngineException.Kind.NOT_FOUND, "There is no app '" + key + "'");
        }
        return s;
    }

    /** The first app, used when only one is running or none is named. */
    public synchronized Slot first() {
        return slots.values().iterator().next();
    }

    /** The engine for the current version of an app. */
    public Engine engine(String key) {
        Slot s = slot(key);
        return engine(key, s.version());
    }

    /** The engine for the version a case follows. */
    public Engine engine(String key, int version) {
        return engines.computeIfAbsent(key + "#" + version, k -> {
            String def = jdbc.queryForObject("select definition::text from app_versions where app_key = ? and version = ?",
                    String.class, key, version);
            try {
                return new Engine(Yaml.JSON.readValue(def, AppDefinition.class), CLOCK);
            } catch (Exception e) {
                throw new IllegalStateException("Could not read version " + version + " of " + key, e);
            }
        });
    }

    /** Every group of every app, for checking people's groups. */
    public synchronized Set<String> allGroups() {
        Set<String> out = new LinkedHashSet<>();
        slots.values().forEach(s -> out.addAll(s.current().groups().keySet()));
        return out;
    }

    /** Groups mapped to the apps that define them, for the admin screens. */
    public synchronized Map<String, List<String>> groupApps() {
        Map<String, List<String>> out = new TreeMap<>();
        slots.values().forEach(s -> s.current().groups().keySet().forEach(g -> out.computeIfAbsent(g, x -> new ArrayList<>()).add(s.current().app().name())));
        return out;
    }

    private static String json(Object o) {
        try {
            return Yaml.JSON.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
