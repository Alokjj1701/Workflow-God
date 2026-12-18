package io.workflowgod.core.engine;

import java.util.Set;

public record User(String id, String name, Set<String> groups) {
    public boolean inAny(Iterable<String> wanted) {
        for (String g : wanted) {
            if (groups.contains(g)) {
                return true;
            }
        }
        return false;
    }
}
