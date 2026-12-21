package io.workflowgod.core.engine;

import io.workflowgod.core.model.WorkingHours;

import java.time.Duration;

/** Reads due_in values: 30m, 8h, 2d, 1w (calendar time). */
public final class Durations {

    private Durations() {
    }

    public static Duration parse(String s) {
        if (s == null || !s.matches("[1-9][0-9]*[mhdw]")) {
            throw new IllegalArgumentException("A due time looks like 30m, 8h, 2d or 1w");
        }
        long n = Long.parseLong(s.substring(0, s.length() - 1));
        return switch (s.charAt(s.length() - 1)) {
            case 'm' -> Duration.ofMinutes(n);
            case 'h' -> Duration.ofHours(n);
            case 'd' -> Duration.ofDays(n);
            default -> Duration.ofDays(7 * n);
        };
    }

    /** A due_in as working time: hours and minutes as they are, a day is one working day, a week the working days of a week. */
    public static Duration working(String s, WorkingHours wh) {
        long n = Long.parseLong(s.substring(0, s.length() - 1));
        return switch (s.charAt(s.length() - 1)) {
            case 'd' -> wh.dayLength().multipliedBy(n);
            case 'w' -> wh.dayLength().multipliedBy(n * wh.days().size());
            default -> parse(s);
        };
    }

    /** In words: 2 days, 8 hours. */
    public static String words(String s) {
        long n = Long.parseLong(s.substring(0, s.length() - 1));
        String unit = switch (s.charAt(s.length() - 1)) {
            case 'm' -> "minute";
            case 'h' -> "hour";
            case 'd' -> "day";
            default -> "week";
        };
        return n + " " + unit + (n == 1 ? "" : "s");
    }
}
