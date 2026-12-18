package io.workflowgod.core.form;

import io.workflowgod.core.model.FieldDef;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Objects;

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
            default -> raw.toString();
        };
    }

    public static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) {
            return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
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
            default -> {
                String s = v.toString();
                yield s.length() > 80 ? s.substring(0, 77) + "..." : s;
            }
        };
    }
}
