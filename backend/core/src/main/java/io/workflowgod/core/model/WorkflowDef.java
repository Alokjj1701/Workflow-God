package io.workflowgod.core.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public record WorkflowDef(String key, String title, List<StepDef> steps, String file) {

    /** A step runs one task. Its key is the task key. */
    public record StepDef(String key, String task, List<String> after, String when) {
    }

    public StepDef step(String key) {
        return steps.stream().filter(s -> s.key().equals(key)).findFirst().orElse(null);
    }

    /** Steps that come after this one, directly or through other steps. */
    public Set<String> downstreamOf(String stepKey) {
        Set<String> found = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>(List.of(stepKey));
        while (!queue.isEmpty()) {
            String current = queue.remove(0);
            for (StepDef s : steps) {
                if (s.after().contains(current) && found.add(s.key())) {
                    queue.add(s.key());
                }
            }
        }
        return found;
    }

    /** Steps that come before this one, directly or through other steps. */
    public Set<String> upstreamOf(String stepKey) {
        Set<String> found = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>(List.of(stepKey));
        while (!queue.isEmpty()) {
            StepDef s = step(queue.remove(0));
            if (s == null) {
                continue;
            }
            for (String a : s.after()) {
                if (found.add(a)) {
                    queue.add(a);
                }
            }
        }
        return found;
    }
}
