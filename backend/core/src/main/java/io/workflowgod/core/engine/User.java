package io.workflowgod.core.engine;

import java.util.Set;

/**
 * A person as the engine sees them. {@code admin} is the platform admin role: admins can reopen,
 * edit answers and reassign in every app, besides anyone in an app's {@code admins} groups.
 */
public record User(String id, String name, Set<String> groups, boolean admin) {

    public User(String id, String name, Set<String> groups) {
        this(id, name, groups, false);
    }

    public boolean inAny(Iterable<String> wanted) {
        for (String g : wanted) {
            if (groups.contains(g)) {
                return true;
            }
        }
        return false;
    }
}
