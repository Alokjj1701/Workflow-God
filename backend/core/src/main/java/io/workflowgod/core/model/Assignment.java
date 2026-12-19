package io.workflowgod.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Who a task goes to, from its {@code assigned_to}:
 * <ul>
 *   <li>{@code group:Legal} a fixed group;</li>
 *   <li>{@code group:Procurement_{region}} a group picked from the case's answers: the value of the
 *       field {@code region} (say "India") is put in, giving Procurement_India. Spaces and punctuation
 *       in the value are dropped, so "North America" gives Procurement_NorthAmerica;</li>
 *   <li>{@code starter} the person who started the case.</li>
 * </ul>
 */
public record Assignment(Kind kind, String groupTemplate) {

    public enum Kind { GROUP, STARTER }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-z][a-z0-9_]*)}");

    public static Assignment parse(String spec) {
        if ("starter".equals(spec)) {
            return new Assignment(Kind.STARTER, null);
        }
        return new Assignment(Kind.GROUP, spec.startsWith("group:") ? spec.substring("group:".length()) : spec);
    }

    /** Field keys the group name depends on. */
    public List<String> fieldKeys() {
        List<String> keys = new ArrayList<>();
        if (groupTemplate != null) {
            Matcher m = PLACEHOLDER.matcher(groupTemplate);
            while (m.find()) {
                keys.add(m.group(1));
            }
        }
        return keys;
    }

    public boolean dynamic() {
        return !fieldKeys().isEmpty();
    }

    /** The group for these answers, or null when a placeholder field has no answer. */
    public String resolve(Map<String, Object> answers) {
        if (groupTemplate == null) {
            return null;
        }
        Matcher m = PLACEHOLDER.matcher(groupTemplate);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Object v = answers.get(m.group(1));
            if (v == null || clean(v.toString()).isEmpty()) {
                return null;
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(clean(v.toString())));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** The group a given value would give, for checking every option of a choice field. */
    public String withValue(String field, String value) {
        return groupTemplate.replace("{" + field + "}", clean(value));
    }

    public static String clean(String value) {
        return value.replaceAll("[^A-Za-z0-9_]", "");
    }
}
