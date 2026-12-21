package io.workflowgod.server.auth;

import io.workflowgod.core.engine.EngineException;
import io.workflowgod.server.app.AppRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Signing in and looking after people: what the People screen and the sign-in screen call.
 * Admins can't lock themselves out: there is always at least one active admin, and nobody can
 * take away their own admin role or switch themselves off.
 */
@Service
public class Accounts {

    static final int MAX_FAILURES = 10;
    static final Duration LOCK = Duration.ofMinutes(15);

    private final Directory directory;
    private final Sessions sessions;
    private final AppRegistry apps;

    public Accounts(Directory directory, Sessions sessions, AppRegistry apps) {
        this.directory = directory;
        this.sessions = sessions;
        this.apps = apps;
    }

    // ---------------------------------------------------------------- signing in

    public record SignedIn(Directory.Person person, String token) {
    }

    /** Checks a password. The message never says which half was wrong, so ids can't be guessed. */
    public SignedIn login(String login, String password, String userAgent) {
        Directory.Person p = directory.findLogin(login).orElse(null);
        Instant now = Instant.now();
        if (p != null && p.locked(now)) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Too many wrong passwords. Try again in 15 minutes, or ask an admin to reset it");
        }
        if (p == null || !p.active() || !Passwords.matches(password, p.passwordHash())) {
            if (p != null && p.active()) {
                directory.loginFailed(p.id(), MAX_FAILURES, now.plus(LOCK));
                if (directory.find(p.id()).map(x -> x.locked(now)).orElse(false)) {
                    directory.log(null, "user.locked", p.id(), "Locked for " + LOCK.toMinutes() + " minutes after " + MAX_FAILURES + " wrong passwords");
                }
            }
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "That user id or password isn't right");
        }
        directory.loginSucceeded(p.id());
        return new SignedIn(directory.find(p.id()).orElseThrow(), sessions.create(p.id(), userAgent));
    }

    /**
     * Signs in someone the company's sign-in proxy vouches for, by user id or email. With
     * {@code autoCreate}, someone new is added as a worker with no teams, and the history says so.
     */
    @Transactional
    public SignedIn ssoLogin(String identity, String displayName, boolean autoCreate, String userAgent) {
        Directory.Person p = directory.findLogin(identity).orElse(null);
        if (p == null) {
            if (!autoCreate) {
                throw new EngineException(EngineException.Kind.NOT_ALLOWED, "You signed in with the company account " + identity
                        + ", but there is no Workflow God account for it. Ask an admin to add you");
            }
            String id = identity.contains("@") ? identity.substring(0, identity.indexOf('@')) : identity;
            id = id.replaceAll("[^a-z0-9._-]", ".").replaceAll("^[^a-z]+", "");
            if (id.isEmpty() || directory.find(id).isPresent()) {
                id = (id.isEmpty() ? "user" : id) + "." + Integer.toHexString(identity.hashCode() & 0xfff);
            }
            String name = displayName == null || displayName.isBlank() ? identity : displayName.strip();
            directory.insert(id, name, identity.contains("@") ? identity : null, Directory.Role.worker, false,
                    Passwords.hash(Passwords.random()), false, Set.of());
            directory.log(null, "user.created", id, "worker, added by company sign-in");
            p = directory.find(id).orElseThrow();
        }
        if (!p.active()) {
            throw new EngineException(EngineException.Kind.NOT_ALLOWED, "Your Workflow God account is switched off. Ask an admin");
        }
        directory.loginSucceeded(p.id());
        return new SignedIn(directory.find(p.id()).orElseThrow(), sessions.create(p.id(), userAgent));
    }

    @Transactional
    public void changePassword(Directory.Person me, String current, String next, String keepToken) {
        if (!Passwords.matches(current, me.passwordHash())) {
            throw new EngineException(EngineException.Kind.INVALID, "Your current password isn't right", Map.of("current", "Not right"));
        }
        String problem = Passwords.problem(next, me.id(), me.name());
        if (problem != null) {
            throw new EngineException(EngineException.Kind.INVALID, problem, Map.of("password", problem));
        }
        if (Passwords.matches(next, me.passwordHash())) {
            throw new EngineException(EngineException.Kind.INVALID, "Choose a password you haven't used here", Map.of("password", "Same as before"));
        }
        directory.setPassword(me.id(), Passwords.hash(next), false);
        sessions.endAll(me.id(), keepToken);
        directory.log(me.id(), "password.changed", me.id(), null);
    }

    // ---------------------------------------------------------------- admin

    /** What an admin sends to create or change a person. Null fields keep their value on update. */
    public record PersonRequest(String id, String name, String email, String role, List<String> groups, String password, Boolean test) {
    }

    /** A created person, with the password to give them when one was made up. */
    public record Created(Directory.Person person, String temporaryPassword) {
    }

    @Transactional
    public Created create(Directory.Person admin, PersonRequest req) {
        String id = req.id() == null ? "" : req.id().strip().toLowerCase();
        Directory.requireId(id);
        if (directory.find(id).isPresent()) {
            throw new EngineException(EngineException.Kind.CONFLICT, "There is already someone with the id " + id, Map.of("id", "Taken"));
        }
        String name = requireName(req.name());
        Directory.Role role = role(req.role(), Directory.Role.worker);
        Set<String> groups = groups(req.groups());
        String temp = null;
        String password = req.password();
        if (password == null || password.isBlank()) {
            password = temp = Passwords.random();
        } else if (Passwords.problem(password, id, name) != null) {
            String problem = Passwords.problem(password, id, name);
            throw new EngineException(EngineException.Kind.INVALID, problem, Map.of("password", problem));
        }
        checkEmail(id, req.email());
        directory.insert(id, name, req.email(), role, Boolean.TRUE.equals(req.test()), Passwords.hash(password), true, groups);
        directory.log(admin.id(), "user.created", id, role + " in " + String.join(", ", groups));
        return new Created(directory.find(id).orElseThrow(), temp);
    }

    @Transactional
    public Directory.Person update(Directory.Person admin, String id, PersonRequest req) {
        Directory.Person p = existing(id);
        String name = req.name() == null ? p.name() : requireName(req.name());
        String email = req.email() == null ? p.email() : req.email();
        Directory.Role role = req.role() == null ? p.role() : role(req.role(), p.role());
        Set<String> groups = req.groups() == null ? p.groups() : groups(req.groups());
        if (p.role() == Directory.Role.admin && role != Directory.Role.admin) {
            if (p.id().equals(admin.id())) {
                throw new EngineException(EngineException.Kind.CONFLICT, "You can't take away your own admin role. Ask another admin");
            }
            if (p.active() && directory.activeAdminCount() <= 1) {
                throw new EngineException(EngineException.Kind.CONFLICT, "Keep at least one admin, or nobody could look after people and designs");
            }
        }
        checkEmail(id, email);
        directory.update(id, name, email, role, groups);
        if (role != p.role()) {
            sessions.endAll(id, null); // a new role starts with a fresh sign-in
        }
        directory.log(admin.id(), "user.updated", id, role + " in " + String.join(", ", groups));
        return directory.find(id).orElseThrow();
    }

    @Transactional
    public Directory.Person setActive(Directory.Person admin, String id, boolean active) {
        Directory.Person p = existing(id);
        if (!active && p.id().equals(admin.id())) {
            throw new EngineException(EngineException.Kind.CONFLICT, "You can't switch off your own account");
        }
        if (!active && p.role() == Directory.Role.admin && p.active() && directory.activeAdminCount() <= 1) {
            throw new EngineException(EngineException.Kind.CONFLICT, "Keep at least one active admin");
        }
        directory.setActive(id, active);
        if (!active) {
            sessions.endAll(id, null);
        }
        directory.log(admin.id(), active ? "user.activated" : "user.deactivated", id, null);
        return directory.find(id).orElseThrow();
    }

    /** Gives a person a new temporary password, signs them out everywhere, and returns the password once. */
    @Transactional
    public String resetPassword(Directory.Person admin, String id) {
        existing(id);
        String temp = Passwords.random();
        directory.setPassword(id, Passwords.hash(temp), true);
        sessions.endAll(id, null);
        directory.log(admin.id(), "password.reset", id, null);
        return temp;
    }

    public record ImportResult(int created, int updated, int unchanged, List<String> problems, List<Created> withTemporaryPasswords) {
    }

    /**
     * Creates or updates people from CSV. Columns (header row needed, any order): id, name, email,
     * role, groups, password. Groups are separated by ';'. Nothing is saved if any row has a problem,
     * so the file can be fixed and loaded again.
     *
     * @param defaultPassword password for new people whose row has none; null to make one up for each
     * @param markTest        mark everyone in the file as test data
     */
    @Transactional
    public ImportResult importCsv(Directory.Person admin, String csv, String defaultPassword, boolean markTest) {
        List<String> problems = new ArrayList<>();
        List<Map<String, String>> rows = parseCsv(csv, problems);
        Map<String, String> hashes = new HashMap<>();
        Set<String> known = apps.allGroups();
        Set<String> seen = new HashSet<>();
        record Row(int line, String id, String name, String email, Directory.Role role, Set<String> groups, String password) {
        }
        List<Row> valid = new ArrayList<>();
        int line = 1;
        for (Map<String, String> r : rows) {
            line++;
            String id = r.getOrDefault("id", "").strip().toLowerCase();
            String where = "Line " + line + (id.isEmpty() ? "" : " (" + id + ")") + ": ";
            if (!id.matches("[a-z][a-z0-9_.-]{0,62}")) {
                problems.add(where + "the id should be lower case letters, digits, '.', '_' or '-', starting with a letter");
                continue;
            }
            if (!seen.add(id)) {
                problems.add(where + "this id is in the file twice");
                continue;
            }
            String name = r.getOrDefault("name", "").strip();
            if (name.isEmpty()) {
                problems.add(where + "a name is needed");
                continue;
            }
            Directory.Role role;
            try {
                role = role(r.get("role"), Directory.Role.worker);
            } catch (EngineException e) {
                problems.add(where + e.getMessage());
                continue;
            }
            Set<String> groups = new LinkedHashSet<>();
            for (String g : r.getOrDefault("groups", "").split("[;|]")) {
                if (!g.isBlank()) {
                    groups.add(g.strip());
                }
            }
            List<String> unknown = groups.stream().filter(g -> !known.contains(g)).toList();
            if (!unknown.isEmpty()) {
                problems.add(where + "no app has the group" + (unknown.size() > 1 ? "s " : " ") + String.join(", ", unknown));
                continue;
            }
            String password = r.getOrDefault("password", "").strip();
            if (!password.isEmpty() && Passwords.problem(password, id, name) != null) {
                problems.add(where + "password: " + Passwords.problem(password, id, name));
                continue;
            }
            valid.add(new Row(line, id, name, r.getOrDefault("email", "").strip(), role, groups, password));
        }
        if (defaultPassword != null && !defaultPassword.isBlank() && Passwords.problem(defaultPassword) != null) {
            problems.add("Default password: " + Passwords.problem(defaultPassword));
        }
        if (!problems.isEmpty()) {
            return new ImportResult(0, 0, 0, problems, List.of());
        }
        int created = 0, updated = 0, unchanged = 0;
        List<Created> temps = new ArrayList<>();
        for (Row r : valid) {
            Directory.Person existing = directory.find(r.id()).orElse(null);
            if (existing == null) {
                String pw = !r.password().isEmpty() ? r.password() : defaultPassword != null && !defaultPassword.isBlank() ? defaultPassword : null;
                String temp = null;
                if (pw == null) {
                    pw = temp = Passwords.random();
                }
                String hash = temp != null ? Passwords.hash(pw) : hashes.computeIfAbsent(pw, Passwords::hash);
                directory.insert(r.id(), r.name(), r.email(), r.role(), markTest, hash, !markTest, r.groups());
                created++;
                if (temp != null) {
                    temps.add(new Created(directory.find(r.id()).orElseThrow(), temp));
                }
            } else {
                boolean same = existing.name().equals(r.name()) && Objects.equals(blank(existing.email()), blank(r.email()))
                        && existing.role() == r.role() && existing.groups().equals(r.groups());
                if (same) {
                    unchanged++;
                    continue;
                }
                if (existing.role() == Directory.Role.admin && r.role() != Directory.Role.admin && existing.id().equals(admin.id())) {
                    return new ImportResult(0, 0, 0, List.of("Line " + r.line() + " (" + r.id() + "): you can't take away your own admin role"), List.of());
                }
                directory.update(r.id(), r.name(), r.email(), r.role(), r.groups());
                updated++;
            }
        }
        if (directory.activeAdminCount() < 1) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This file would leave no active admin");
        }
        directory.log(admin.id(), "users.imported", null, created + " created, " + updated + " updated" + (markTest ? " (test data)" : ""));
        return new ImportResult(created, updated, unchanged, List.of(), temps);
    }

    @Transactional
    public int deleteTestUsers(Directory.Person admin) {
        if (admin.test()) {
            throw new EngineException(EngineException.Kind.CONFLICT, "You're signed in as a test user, so you'd delete yourself. Sign in as a real admin");
        }
        int n = directory.deleteTestUsers();
        if (directory.activeAdminCount() < 1) {
            throw new EngineException(EngineException.Kind.CONFLICT, "This would leave no active admin");
        }
        directory.log(admin.id(), "users.test_deleted", null, n + " removed");
        return n;
    }

    // ---------------------------------------------------------------- helpers

    private Directory.Person existing(String id) {
        return directory.find(id).orElseThrow(() -> new EngineException(EngineException.Kind.NOT_FOUND, "There is nobody with the id " + id));
    }

    private static String requireName(String name) {
        if (name == null || name.isBlank()) {
            throw new EngineException(EngineException.Kind.INVALID, "A name is needed", Map.of("name", "Required"));
        }
        if (name.length() > 120) {
            throw new EngineException(EngineException.Kind.INVALID, "Keep the name under 120 characters", Map.of("name", "Too long"));
        }
        return name.strip();
    }

    private static Directory.Role role(String role, Directory.Role fallback) {
        if (role == null || role.isBlank()) {
            return fallback;
        }
        try {
            return Directory.Role.valueOf(role.strip().toLowerCase());
        } catch (IllegalArgumentException e) {
            throw new EngineException(EngineException.Kind.INVALID, "The role is admin or worker", Map.of("role", "admin or worker"));
        }
    }

    private Set<String> groups(List<String> wanted) {
        Set<String> out = new TreeSet<>();
        Set<String> known = apps.allGroups();
        for (String g : wanted == null ? List.<String>of() : wanted) {
            if (g == null || g.isBlank()) {
                continue;
            }
            if (!known.contains(g.strip())) {
                throw new EngineException(EngineException.Kind.INVALID, "No app has a group called " + g, Map.of("groups", "Unknown group " + g));
            }
            out.add(g.strip());
        }
        return out;
    }

    private void checkEmail(String id, String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        if (!email.strip().matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
            throw new EngineException(EngineException.Kind.INVALID, "That email address doesn't look right", Map.of("email", "Not an email address"));
        }
        directory.findLogin(email).filter(p -> !p.id().equals(id)).ifPresent(p -> {
            throw new EngineException(EngineException.Kind.CONFLICT, "Someone else already has that email address", Map.of("email", "Taken"));
        });
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** A small CSV reader: quoted fields with "" for a quote, header row first. */
    static List<Map<String, String>> parseCsv(String csv, List<String> problems) {
        List<Map<String, String>> out = new ArrayList<>();
        if (csv == null || csv.isBlank()) {
            problems.add("The file is empty");
            return out;
        }
        List<List<String>> lines = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new StringReader(csv.replace("\uFEFF", "")))) {
            String l;
            StringBuilder pending = null;
            while ((l = r.readLine()) != null) {
                String text = pending == null ? l : pending + "\n" + l;
                if (count(text, '"') % 2 == 1) {
                    pending = new StringBuilder(text);
                    continue;
                }
                pending = null;
                if (!text.isBlank()) {
                    lines.add(split(text));
                }
            }
        } catch (IOException e) {
            problems.add("The file couldn't be read");
            return out;
        }
        if (lines.isEmpty()) {
            problems.add("The file is empty");
            return out;
        }
        List<String> header = lines.get(0).stream().map(h -> h.strip().toLowerCase()).toList();
        if (!header.contains("id") || !header.contains("name")) {
            problems.add("The first row should name the columns: id, name, email, role, groups, password");
            return out;
        }
        for (List<String> cells : lines.subList(1, lines.size())) {
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < header.size() && i < cells.size(); i++) {
                row.put(header.get(i), cells.get(i));
            }
            out.add(row);
        }
        if (out.size() > 20_000) {
            problems.add("Load at most 20,000 people at a time");
        }
        return out;
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }

    private static List<String> split(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                cells.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        cells.add(cur.toString());
        return cells;
    }
}
