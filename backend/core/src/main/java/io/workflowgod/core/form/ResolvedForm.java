package io.workflowgod.core.form;

import java.util.List;

/**
 * A task's form as one person sees it right now: hidden sections and fields are left out,
 * and conditions are already worked out. The browser only draws what is here.
 */
public record ResolvedForm(List<Section> sections) {

    public record Section(String title, List<Field> fields) {
    }

    public record Field(
            String key,
            String label,
            String type,
            String help,
            List<String> options,
            boolean required,
            boolean editable,
            Object value) {
    }

    public List<Field> allFields() {
        return sections.stream().flatMap(s -> s.fields().stream()).toList();
    }
}
