package io.workflowgod.server.design;

import com.fasterxml.jackson.databind.JsonNode;
import io.workflowgod.core.engine.User;
import io.workflowgod.core.load.Yaml;
import io.workflowgod.server.design.DesignService.ChangeView;
import io.workflowgod.server.design.DesignService.ProblemView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The people file (sample-users.yaml) as part of a design draft: read it strictly, keep at least
 * one admin, never let an admin take away their own rights, and say in words what changes.
 */
final class People {

    static final String FILE = "sample-users.yaml";
    static final Pattern ID = Pattern.compile("[a-z][a-z0-9_.-]{0,40}");
    private static final Set<String> KNOWN = Set.of("name", "groups");

    private People() {
    }

    record Parsed(Map<String, User> people, List<ProblemView> problems) {
        boolean ok() {
            return problems.stream().noneMatch(p -> p.severity().equals("ERROR"));
        }
    }

    /** {@code groups} is null when the rest of the design couldn't be read, so groups aren't checked. */
    static Parsed parse(String content, Collection<String> groups) {
        Map<String, User> people = new LinkedHashMap<>();
        List<ProblemView> problems = new ArrayList<>();
        JsonNode root;
        try {
            root = content == null || content.isBlank() ? null : Yaml.YAML.readTree(content);
        } catch (Exception e) {
            problems.add(error(null, "The people file isn't valid YAML: " + firstLine(e.getMessage())));
            return new Parsed(people, problems);
        }
        if (root == null || !root.isObject()) {
            problems.add(error(null, "The people file should list people by id, e.g. asha: { name: Asha Rao, groups: [Requesters] }"));
            return new Parsed(people, problems);
        }
        for (Iterator<Map.Entry<String, JsonNode>> it = root.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            String id = e.getKey();
            JsonNode v = e.getValue();
            if (!ID.matcher(id).matches()) {
                problems.add(error(id, "A person's id should be lower case letters, digits, '.', '_' or '-', starting with a letter"));
                continue;
            }
            if (v == null || !v.isObject()) {
                problems.add(error(id, "Give " + id + " a name and groups, e.g. { name: Asha Rao, groups: [Requesters] }"));
                continue;
            }
            v.fieldNames().forEachRemaining(k -> {
                if (!KNOWN.contains(k)) {
                    problems.add(warning(id, "'" + k + "' isn't used for people and will be ignored"));
                }
            });
            String name = v.path("name").isTextual() ? v.path("name").asText().strip() : "";
            if (name.isEmpty()) {
                problems.add(error(id, id + " needs a name"));
            }
            Set<String> gs = new LinkedHashSet<>();
            JsonNode g = v.path("groups");
            if (g.isTextual()) {
                gs.add(g.asText());
            } else if (g.isArray()) {
                g.forEach(x -> gs.add(x.asText()));
            } else if (!g.isMissingNode() && !g.isNull()) {
                problems.add(error(id, "groups should be a list, e.g. [Reviewers, Legal]"));
            }
            if (groups != null) {
                for (String x : gs) {
                    if (!groups.contains(x)) {
                        problems.add(error(id, "There is no group '" + x + "'. Groups are: " + String.join(", ", groups)));
                    }
                }
            }
            if (gs.isEmpty()) {
                problems.add(warning(id, (name.isEmpty() ? id : name) + " is in no group, so they won't see any tasks"));
            }
            people.put(id, new User(id, name.isEmpty() ? id : name, gs));
        }
        if (people.isEmpty() && problems.isEmpty()) {
            problems.add(error(null, "There are no people"));
        }
        return new Parsed(people, problems);
    }

    /** Lock-out rules. {@code by} is the admin making the change, or null when nobody in particular. */
    static List<ProblemView> safety(Map<String, User> people, List<String> adminGroups, User by) {
        List<ProblemView> out = new ArrayList<>();
        if (people.values().stream().noneMatch(u -> u.inAny(adminGroups))) {
            out.add(error(null, "Nobody would be an admin, so nobody could change the design again. Keep at least one person in "
                    + String.join(" or ", adminGroups)));
        } else if (by != null && (!people.containsKey(by.id()) || !people.get(by.id()).inAny(adminGroups))) {
            out.add(error(by.id(), "This would take away your own admin rights. Ask another admin to make that change"));
        }
        return out;
    }

    static List<ChangeView> diff(Map<String, User> before, Map<String, User> after, List<String> adminsBefore, List<String> adminsAfter) {
        List<ChangeView> out = new ArrayList<>();
        for (User u : after.values()) {
            User old = before.get(u.id());
            if (old == null) {
                out.add(new ChangeView("NEEDS_CARE", "New person " + u.name() + " (" + u.id() + ")"
                        + (u.groups().isEmpty() ? ", in no group." : ", in " + String.join(", ", u.groups()) + ".")));
                continue;
            }
            if (!Objects.equals(old.name(), u.name())) {
                out.add(new ChangeView("SMALL", old.name() + " is renamed to " + u.name() + (u.name().endsWith(".") ? "" : ".")));
            }
            List<String> joined = u.groups().stream().filter(x -> !old.groups().contains(x)).toList();
            List<String> left = old.groups().stream().filter(x -> !u.groups().contains(x)).toList();
            if (!joined.isEmpty()) {
                out.add(new ChangeView("NEEDS_CARE", u.name() + " joins " + String.join(", ", joined)
                        + ": they'll see that group's open tasks at once."));
            }
            if (!left.isEmpty()) {
                out.add(new ChangeView("NEEDS_CARE", u.name() + " leaves " + String.join(", ", left)
                        + ": that group's tasks leave their list at once."));
            }
            boolean wasAdmin = old.inAny(adminsBefore), isAdmin = u.inAny(adminsAfter);
            if (wasAdmin != isAdmin) {
                out.add(new ChangeView("NEEDS_CARE", u.name() + (isAdmin ? " becomes an admin." : " is no longer an admin.")));
            }
        }
        for (User old : before.values()) {
            if (!after.containsKey(old.id())) {
                out.add(new ChangeView("NEEDS_CARE", old.name() + " (" + old.id() + ") is removed. Tasks they already did keep their name."));
            }
        }
        return out;
    }

    private static ProblemView error(String where, String message) {
        return new ProblemView("ERROR", FILE, where, message);
    }

    private static ProblemView warning(String where, String message) {
        return new ProblemView("WARNING", FILE, where, message);
    }

    private static String firstLine(String s) {
        return s == null ? "" : s.lines().findFirst().orElse("");
    }
}
