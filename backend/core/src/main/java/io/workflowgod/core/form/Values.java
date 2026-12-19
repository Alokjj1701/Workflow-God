package io.workflowgod.core.form;

import io.workflowgod.core.model.FieldDef;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Turns what a browser sends into typed answers, and answers into plain words. */
public final class Values {

    private Values() {
    }

    /** Coerces a raw value to the field's type. Returns the typed value or throws with a plain message. */
    public static Object coerce(FieldDef f, Object raw) {
        if (raw == null || (raw instanceof String s && s.isBlank())) {
            return null;
        }
        return switch (f.type()) {
            case "number", "money" -> {
                try {
                    yield raw instanceof Number n ? new BigDecimal(n.toString()) : new BigDecimal(raw.toString().replace(",", "").trim());
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(f.label() + " must be a number");
                }
            }
            case "yes_no" -> {
                if (raw instanceof Boolean b) {
                    yield b;
                }
                String s = raw.toString().trim().toLowerCase(Locale.ROOT);
                if (s.equals("true") || s.equals("yes")) {
                    yield true;
                }
                if (s.equals("false") || s.equals("no")) {
                    yield false;
                }
                throw new IllegalArgumentException(f.label() + " must be yes or no");
            }
            case "date" -> {
                try {
                    yield LocalDate.parse(raw.toString().trim()).toString();
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException(f.label() + " must be a date like 2027-01-31");
                }
            }
            case "choice" -> {
                String s = raw.toString();
                if (!f.options().contains(s)) {
                    throw new IllegalArgumentException(f.label() + " must be one of: " + String.join(", ", f.options()));
                }
                yield s;
            }
            case "multi_choice" -> {
                List<?> picked = raw instanceof List<?> l ? l : List.of(raw.toString().split("\\s*,\\s*"));
                Set<String> wanted = new LinkedHashSet<>();
                for (Object o : picked) {
                    if (o == null || o.toString().isBlank()) {
                        continue;
                    }
                    if (!f.options().contains(o.toString())) {
                        throw new IllegalArgumentException(f.label() + ": '" + o + "' is not one of the options");
                    }
                    wanted.add(o.toString());
                }
                List<String> ordered = f.options().stream().filter(wanted::contains).toList();
                yield ordered.isEmpty() ? null : ordered;
            }
            case "file" -> {
                List<?> items = raw instanceof List<?> l ? l : List.of(raw);
                List<Map<String, Object>> files = new ArrayList<>();
                for (Object o : items) {
                    if (o instanceof Map<?, ?> m && m.get("id") != null) {
                        Map<String, Object> file = new LinkedHashMap<>();
                        file.put("id", m.get("id").toString());
                        file.put("name", m.get("name") == null ? "file" : m.get("name").toString());
                        if (m.get("size") instanceof Number n) {
                            file.put("size", n.longValue());
                        }
                        files.add(file);
                    } else if (o instanceof String id && !id.isBlank()) {
                        files.add(new LinkedHashMap<>(Map.of("id", id, "name", "file")));
                    } else if (o != null) {
                        throw new IllegalArgumentException(f.label() + " should be a list of uploaded files");
                    }
                }
                yield files.isEmpty() ? null : files;
            }
            case "table" -> throw new IllegalArgumentException("Tables are read with coerceTable");
            default -> raw.toString();
        };
    }

    /** One problem in one cell of a table, or in the table as a whole when {@code row} is null. */
    public record CellProblem(Integer row, String column, String message) {
    }

    /**
     * Reads a table (editable grid): a list of rows, each a map from column field key to value.
     * Each cell is converted to its column's type. Rows with every cell empty are dropped.
     */
    public static List<Map<String, Object>> coerceTable(FieldDef table, Map<String, FieldDef> columns, Object raw, Object currentRows, List<CellProblem> problems) {
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof List<?> rows)) {
            throw new IllegalArgumentException(table.label() + " should be a list of rows");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object r : rows) {
            if (!(r instanceof Map<?, ?> cells)) {
                throw new IllegalArgumentException(table.label() + " should be a list of rows");
            }
            Map<String, Object> row = new LinkedHashMap<>();
            boolean any = false;
            for (String col : table.columns()) {
                FieldDef c = columns.get(col);
                if (c == null) {
                    continue;
                }
                try {
                    Object v = coerce(c, cells.get(col));
                    row.put(col, v);
                    any |= v != null;
                } catch (IllegalArgumentException e) {
                    problems.add(new CellProblem(out.size() + 1, col, e.getMessage()));
                    any = true;
                }
            }
            if (any) {
                // Result columns are filled by child cases, never by the person: keep what the row had.
                if (!table.resultColumns().isEmpty() && currentRows instanceof List<?> before && out.size() < before.size()
                        && before.get(out.size()) instanceof Map<?, ?> old) {
                    for (String rc : table.resultColumns()) {
                        if (old.get(rc) != null) {
                            row.put(rc, old.get(rc));
                        }
                    }
                }
                out.add(row);
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** Puts numbers in one form, so two answers compare by value whatever way they were stored. */
    static Object normal(Object v) {
        if (v instanceof Number n) {
            return new BigDecimal(n.toString()).stripTrailingZeros();
        }
        if (v instanceof List<?> l) {
            return l.stream().map(Values::normal).toList();
        }
        if (v instanceof Map<?, ?> m) {
            Map<Object, Object> out = new LinkedHashMap<>();
            m.forEach((k, x) -> {
                if (x != null) {
                    out.put(k, normal(x));
                }
            });
            return out;
        }
        return v;
    }

    public static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        }
        if (a instanceof List<?> || a instanceof Map<?, ?>) {
            return Objects.equals(normal(a), normal(b));
        }
        return Objects.equals(a, b);
    }

    /** An answer as a person would read it, for the audit trail and reports. */
    public static String display(FieldDef f, Object v) {
        if (v == null || (v instanceof String s && s.isEmpty())) {
            return "empty";
        }
        String type = f == null ? "text" : f.type();
        return switch (type) {
            case "money", "number" -> {
                try {
                    BigDecimal d = new BigDecimal(v.toString());
                    yield NumberFormat.getNumberInstance(Locale.ENGLISH).format(d);
                } catch (NumberFormatException e) {
                    yield v.toString();
                }
            }
            case "yes_no" -> Boolean.TRUE.equals(v) || "true".equals(v.toString()) ? "Yes" : "No";
            case "multi_choice" -> v instanceof List<?> l ? String.join(", ", l.stream().map(String::valueOf).toList()) : v.toString();
            case "file" -> {
                if (!(v instanceof List<?> l)) {
                    yield v.toString();
                }
                yield l.stream().map(x -> x instanceof Map<?, ?> m ? String.valueOf(m.get("name")) : String.valueOf(x))
                        .reduce((x, y) -> x + ", " + y).orElse("empty");
            }
            case "table" -> v instanceof List<?> l ? l.size() + (l.size() == 1 ? " row" : " rows") : v.toString();
            default -> {
                String s = v.toString();
                yield s.length() > 80 ? s.substring(0, 77) + "..." : s;
            }
        };
    }
}
