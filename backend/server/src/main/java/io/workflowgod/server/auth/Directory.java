package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.core.engine.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The user directory: everyone who can sign in, their groups and their role. Plain SQL.
 * People are looked up on every request, so a small cache keeps that cheap; any change clears it on
 * this server, and entries are read again after {@link #CACHE_TTL} so a change made on another server
 * (someone switched off, a new role) is seen within seconds.
 */
@Repository
public class Directory {

    public enum Role { admin, worker }

    /** A person as stored. Never sent to a browser as is: the password hash stays here. */
    public record Person(String id, String name, String email, Role role, boolean active, boolean test,
                         Set<String> groups, String passwordHash, boolean mustChangePassword, boolean emailNotifications,
                         int failedLogins, Instant lockedUntil, Instant lastLoginAt, Instant createdAt) {

        public User asUser() {
            return new User(id, name, groups, role == Role.admin);
        }

        public boolean locked(Instant now) {
            return lockedUntil != null && lockedUntil.isAfter(now);
        }
    }

    private final JdbcTemplate jdbc;
    static final Duration CACHE_TTL = Duration.ofSeconds(15);

    private record Cached(Optional<Person> person, long loadedAt) {
    }

    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private final AdminHistory history;

    public Directory(JdbcTemplate jdbc, AdminHistory history) {
        this.jdbc = jdbc;
        this.history = history;
    }

    private static final String SELECT = """
            select u.id, u.name, u.email, u.role, u.active, u.is_test, u.password_hash, u.must_change_password, u.email_notifications,
                   u.failed_logins, u.locked_until, u.last_login_at, u.created_at,
                   coalesce((select string_agg(g.group_name, '|' order by g.group_name) from user_groups g where g.user_id = u.id), '') as grps
            from users u""";

    private Person row(ResultSet rs) throws SQLException {
        Set<String> groups = new LinkedHashSet<>();
        for (String g : rs.getString("grps").split("\\|")) {
            if (!g.isBlank()) {
                groups.add(g);
            }
        }
        return new Person(rs.getString("id"), rs.getString("name"), rs.getString("email"), Role.valueOf(rs.getString("role")),
                rs.getBoolean("active"), rs.getBoolean("is_test"), groups, rs.getString("password_hash"), rs.getBoolean("must_change_password"),
                rs.getBoolean("email_notifications"), rs.getInt("failed_logins"), instant(rs.getTimestamp("locked_until")),
                instant(rs.getTimestamp("last_login_at")), instant(rs.getTimestamp("created_at")));
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    public Optional<Person> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        long now = System.nanoTime();
        Cached c = cache.get(id);
        if (c == null || now - c.loadedAt() > CACHE_TTL.toNanos()) {
            Optional<Person> p = jdbc.query(SELECT + " where u.id = ?", rs -> rs.next() ? Optional.of(row(rs)) : Optional.<Person>empty(), id);
            c = new Cached(p, now);
            cache.put(id, c);
        }
        return c.person();
    }

    /** Finds by id or email, for signing in. */
    public Optional<Person> findLogin(String login) {
        if (login == null || login.isBlank()) {
            return Optional.empty();
        }
        String l = login.strip().toLowerCase();
        Optional<Person> byId = find(l);
        if (byId.isPresent()) {
            return byId;
        }
        return jdbc.query(SELECT + " where lower(u.email) = ?", rs -> rs.next() ? Optional.of(row(rs)) : Optional.empty(), l);
    }

    public record Page(List<Person> people, int total) {
    }

    /** Search by name, id or email, filter by group, role and status. */
    public Page search(String q, String group, String role, Boolean active, Boolean test, int offset, int limit) {
        StringBuilder where = new StringBuilder(" where true");
        List<Object> args = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            where.append(" and (u.id ilike ? or u.name ilike ? or u.email ilike ?)");
            String like = "%" + q.strip().replace("%", "\\%").replace("_", "\\_") + "%";
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (group != null && !group.isBlank()) {
            where.append(" and exists (select 1 from user_groups g where g.user_id = u.id and g.group_name = ?)");
            args.add(group);
        }
        if (role != null && !role.isBlank()) {
            where.append(" and u.role = ?");
            args.add(role);
        }
        if (active != null) {
            where.append(" and u.active = ?");
            args.add(active);
        }
        if (test != null) {
            where.append(" and u.is_test = ?");
            args.add(test);
        }
        Integer total = jdbc.queryForObject("select count(*) from users u" + where, Integer.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(Math.max(1, Math.min(limit, 500)));
        pageArgs.add(Math.max(0, offset));
        List<Person> people = jdbc.query(SELECT + where + " order by u.name, u.id limit ? offset ?", (rs, i) -> row(rs), pageArgs.toArray());
        return new Page(people, total == null ? 0 : total);
    }

    /** Active members of a group, for notifications. */
    public List<Person> members(String group) {
        return jdbc.query(SELECT + " where u.active and exists (select 1 from user_groups g where g.user_id = u.id and g.group_name = ?) order by u.id",
                (rs, i) -> row(rs), group);
    }

    public Map<String, Integer> groupCounts() {
        Map<String, Integer> out = new LinkedHashMap<>();
        jdbc.query("select g.group_name, count(*) from user_groups g join users u on u.id = g.user_id where u.active group by g.group_name order by 1",
                rs -> {
                    out.put(rs.getString(1), rs.getInt(2));
                });
        return out;
    }

    public int count() {
        Integer n = jdbc.queryForObject("select count(*) from users", Integer.class);
        return n == null ? 0 : n;
    }

    public boolean anyActiveAdmin() {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists (select 1 from users where role = 'admin' and active)", Boolean.class));
    }

    public int activeAdminCount() {
        Integer n = jdbc.queryForObject("select count(*) from users where role = 'admin' and active", Integer.class);
        return n == null ? 0 : n;
    }

    // ---------------------------------------------------------------- changes

    public void insert(String id, String name, String email, Role role, boolean test, String passwordHash, boolean mustChange, Set<String> groups) {
        jdbc.update("""
                insert into users (id, name, email, role, is_test, password_hash, must_change_password) values (?, ?, ?, ?, ?, ?, ?)""",
                id, name, blankToNull(email), role.name(), test, passwordHash, mustChange);
        setGroups(id, groups);
        cache.remove(id);
    }

    public void update(String id, String name, String email, Role role, Set<String> groups) {
        jdbc.update("update users set name = ?, email = ?, role = ?, updated_at = now() where id = ?", name, blankToNull(email), role.name(), id);
        setGroups(id, groups);
        cache.remove(id);
    }

    public void setGroups(String id, Set<String> groups) {
        jdbc.update("delete from user_groups where user_id = ?", id);
        if (groups != null && !groups.isEmpty()) {
            jdbc.batchUpdate("insert into user_groups (user_id, group_name) values (?, ?)",
                    groups.stream().map(g -> new Object[]{id, g}).toList());
        }
        cache.remove(id);
    }

    public void setActive(String id, boolean active) {
        jdbc.update("update users set active = ?, updated_at = now() where id = ?", active, id);
        if (!active) {
            jdbc.update("delete from sessions where user_id = ?", id);
        }
        cache.remove(id);
    }

    public void setPassword(String id, String hash, boolean mustChange) {
        jdbc.update("update users set password_hash = ?, must_change_password = ?, failed_logins = 0, locked_until = null, updated_at = now() where id = ?",
                hash, mustChange, id);
        cache.remove(id);
    }

    public void setEmailNotifications(String id, boolean on) {
        jdbc.update("update users set email_notifications = ?, updated_at = now() where id = ?", on, id);
        cache.remove(id);
    }

    public void loginFailed(String id, int maxFailures, Instant lockUntil) {
        jdbc.update("""
                update users set failed_logins = failed_logins + 1,
                  locked_until = case when failed_logins + 1 >= ? then ? else locked_until end where id = ?""",
                maxFailures, Timestamp.from(lockUntil), id);
        cache.remove(id);
    }

    public void loginSucceeded(String id) {
        jdbc.update("update users set failed_logins = 0, locked_until = null, last_login_at = now() where id = ?", id);
        cache.remove(id);
    }

    /** Removes people marked as test data, with their sign-ins. Their names stay in case histories. */
    public int deleteTestUsers() {
        int n = jdbc.update("delete from users where is_test");
        cache.clear();
        return n;
    }

    public void log(String actor, String action, String target, String detail) {
        history.log(actor, action, target, detail);
    }

    /** Names for ids, for showing who did what. Unknown ids come back as themselves. */
    public String name(String id) {
        if (id == null) {
            return null;
        }
        return find(id).map(Person::name).orElse(id);
    }

    public void forget(String id) {
        cache.remove(id);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    public static void requireId(String id) {
        if (id == null || !id.matches("[a-z][a-z0-9_.-]{0,62}")) {
            throw new EngineException(EngineException.Kind.INVALID, "A user id is lower case letters, digits, '.', '_' or '-', starting with a letter",
                    Map.of("id", "Not a valid id"));
        }
    }
}
