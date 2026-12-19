package io.workflowgod.core.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One version of an app, as read from its folder of YAML files.
 * Immutable once loaded. Saved as JSON with each app version, so running cases
 * can always be worked on the version they follow.
 */
public record AppDefinition(
        AppInfo app,
        Map<String, GroupDef> groups,
        Map<String, FieldDef> fields,
        Map<String, QuestionSet> questionSets,
        Map<String, TaskDef> tasks,
        Map<String, WorkflowDef> workflows,
        String contentHash) {

    public WorkflowDef startWorkflow() {
        return workflows.get(app.start());
    }

    public WorkflowDef workflow(String key) {
        return workflows.get(key);
    }

    public FieldDef field(String key) {
        return fields.get(key);
    }

    public TaskDef task(String key) {
        return tasks.get(key);
    }

    /** Every field a task's form places, in form order, with its section, after expanding question sets. */
    public List<PlacedField> placedFields(TaskDef task) {
        List<PlacedField> out = new ArrayList<>();
        for (FormSection section : task.form()) {
            for (FieldPlacement p : sectionPlacements(section)) {
                out.add(new PlacedField(section, p));
            }
        }
        return out;
    }

    public List<FieldPlacement> sectionPlacements(FormSection section) {
        List<FieldPlacement> list = new ArrayList<>();
        if (section.include() != null) {
            QuestionSet qs = questionSets.get(section.include());
            if (qs != null) {
                list.addAll(qs.fields());
            }
        }
        list.addAll(section.fields());
        return list;
    }

    /** Fields a task fills in: placed on its form and not read only there. */
    public Set<String> fieldsFilledBy(TaskDef task) {
        Set<String> keys = new LinkedHashSet<>();
        for (PlacedField pf : placedFields(task)) {
            if (!pf.readOnly()) {
                keys.add(pf.placement().field());
            }
        }
        return keys;
    }

    /**
     * Fields a person in these groups may see anywhere in the app. Conditions are ignored here:
     * this is about who is allowed to see a field at all, not whether it shows right now.
     */
    public Set<String> fieldsVisibleTo(Set<String> userGroups) {
        Set<String> keys = new LinkedHashSet<>();
        for (TaskDef task : tasks.values()) {
            for (PlacedField pf : placedFields(task)) {
                if (allowed(pf.section().visibleTo(), userGroups) && allowed(pf.placement().visibleTo(), userGroups)) {
                    keys.add(pf.placement().field());
                    FieldDef f = fields.get(pf.placement().field());
                    if (f != null) {
                        keys.addAll(f.allColumns());
                    }
                }
            }
        }
        return keys;
    }

    public static boolean allowed(List<String> visibleTo, Set<String> userGroups) {
        if (visibleTo == null || visibleTo.isEmpty()) {
            return true;
        }
        for (String g : visibleTo) {
            if (userGroups.contains(g)) {
                return true;
            }
        }
        return false;
    }

    public Map<String, TaskDef> tasksInOrder() {
        Map<String, TaskDef> out = new LinkedHashMap<>();
        tasks.values().stream()
                .sorted((a, b) -> Integer.compare(a.number() == null ? 9999 : a.number(), b.number() == null ? 9999 : b.number()))
                .forEach(t -> out.put(t.key(), t));
        return out;
    }

    public record PlacedField(FormSection section, FieldPlacement placement) {
        public boolean readOnly() {
            return section.readOnly() || Boolean.TRUE.equals(placement.readOnly());
        }
    }
}
